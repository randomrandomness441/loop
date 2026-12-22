import { useEffect, useState } from 'react'
import { api } from './api'
import ClinicList from './ClinicList'
import ClinicPage from './ClinicPage'
import { expiredMessage } from './messages'
import PaymentScreen from './PaymentScreen'
import { formatDay, formatTime } from './time'
import TimerBox from './TimerBox'
import { useCountdown } from './useCountdown'

// Asks the server to free a slot whose time is up. Done when the answer arrives,
// but after 2 seconds at most. A failure is fine: the cleanup job frees the slot later.
function releaseSlot(slotId, userId) {
  const release = api(`/slots/${slotId}/release`, { method: 'POST', userId }).catch(() => null)
  const twoSeconds = new Promise((resolve) => setTimeout(resolve, 2000))
  return Promise.race([release, twoSeconds])
}

// Everything one user sees. It owns the user's slot and its countdown,
// so the timer box stays visible on every page.
export default function BookingArea({ userId, clinic, setClinic }) {
  const [page, setPage] = useState(0) // the page of slots, kept while the payment screen is open
  const [mySlot, setMySlot] = useState(null) // the slot the user is holding or paying for
  const [myClinic, setMyClinic] = useState(null) // the clinic of that slot
  const [paymentOpen, setPaymentOpen] = useState(false) // true while the payment screen is shown
  const [paymentLost, setPaymentLost] = useState(false) // true once a payment request got no answer
  const { secondsLeft, startCountdown } = useCountdown()
  const [message, setMessage] = useState(null)
  // A new object makes the clinic page load its slots again, once waitFor is done.
  const [reload, setReload] = useState({ count: 0, waitFor: null })

  // Time is up while a clinic page or the clinic list is shown. The payment screen handles its own zero.
  useEffect(() => {
    if (mySlot && secondsLeft === 0 && !paymentOpen) checkZero()
  })

  function checkZero() {
    // After a lost payment the slot may be booked. The payment screen asks the server.
    if (paymentLost) setPaymentOpen(true)
    else timeIsUp()
  }

  // Show the message at once; only loading the slots waits for the release.
  function timeIsUp() {
    const release = releaseSlot(mySlot.id, userId)
    forgetMySlot(expiredMessage(mySlot), release)
    // The same user may have booked it in another tab. Then "not charged" would be wrong.
    release.then((slot) => {
      if (slot?.status === 'BOOKED') setMessage(null)
    })
  }

  function keepSlot(slot) {
    setMySlot(slot)
    setMyClinic(clinic)
    startCountdown(slot.secondsLeft)
    setPaymentLost(false) // a new hold has no payments yet
  }

  // Each time slots are loaded or refreshed: the server knows best whether one of them is ours.
  function findMySlot(items) {
    const found = items.find((slot) => slot.mine && slot.status !== 'BOOKED')
    if (found) {
      // The countdown starts only for a new slot or state, so a refresh never adds time.
      if (found.id !== mySlot?.id) keepSlot(found)
      else if (found.status !== mySlot.status) {
        setMySlot(found)
        startCountdown(found.secondsLeft)
      }
      return
    }
    // Booked in another tab: there is no hold left to count down.
    // In all other cases the countdown decides, so the user always gets the message.
    if (items.some((slot) => slot.id === mySlot?.id && slot.status === 'BOOKED')) setMySlot(null)
  }

  function openClinic(newClinic) {
    setClinic(newClinic)
    setPage(0)
    setMessage(null)
  }

  function openMySlot(slot) {
    if (slot.id !== mySlot?.id) keepSlot(slot)
    openPayment()
  }

  function openPayment() {
    setMessage(null)
    setPaymentOpen(true)
  }

  // Shows the slots with fresh data and an optional message.
  function showSlots(newMessage, waitFor = null) {
    if (paymentOpen && clinic?.id !== myClinic.id) openClinic(myClinic)
    setPaymentOpen(false)
    setMessage(newMessage)
    setReload({ count: reload.count + 1, waitFor })
    window.scrollTo(0, 0)
  }

  // The slot is booked or no longer ours: stop the timer and show the slots.
  function forgetMySlot(newMessage, waitFor) {
    setMySlot(null)
    showSlots(newMessage, waitFor)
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
        clinic={myClinic}
        onBack={() => showSlots()}
        onTimeUp={timeIsUp}
        onDone={forgetMySlot}
      />
    )
  }

  return (
    <>
      {mySlot && (
        <TimerBox slot={mySlot} secondsLeft={secondsLeft}>
          <div>
            {myClinic.name}, {formatDay(mySlot.startsAt, mySlot.timeZone)}, {formatTime(mySlot.startsAt, mySlot.timeZone)}
          </div>
          <button className="primary" onClick={openPayment}>
            Continue
          </button>
        </TimerBox>
      )}

      {message && (
        <p className="message error" role="alert">
          {message}
        </p>
      )}

      {clinic ? (
        <ClinicPage
          key={clinic.id}
          userId={userId}
          clinic={clinic}
          page={page}
          setPage={setPage}
          reload={reload}
          onSlots={findMySlot}
          onHeld={(slot) => {
            keepSlot(slot)
            openPayment()
          }}
          onRefused={showSlots}
          onOpenMine={openMySlot}
          onAction={() => setMessage(null)}
          onBack={() => openClinic(null)}
        />
      ) : (
        <ClinicList onOpen={openClinic} />
      )}
    </>
  )
}
