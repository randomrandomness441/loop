// Shows the time left. role="timer" is not read out every second by screen readers.
export default function TimerBox({ slot, secondsLeft, children }) {
  const paying = slot.status === 'PAYING'
  const minutes = Math.floor(secondsLeft / 60)
  const seconds = String(secondsLeft % 60).padStart(2, '0')

  return (
    <div className="timer-box">
      <div>
        <strong>{paying ? 'Time left to pay' : 'Slot held for you'}</strong>
        <div>{paying ? 'Finish the payment before the time runs out.' : 'Click Pay now before the time runs out.'}</div>
        {children}
      </div>
      <span className="countdown" role="timer">
        {minutes}:{seconds}
      </span>
    </div>
  )
}
