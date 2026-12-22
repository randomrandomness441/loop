import { useEffect, useState } from 'react'

// The only countdown in the app. It remembers a deadline and compares it with
// the clock, instead of subtracting 1 each second, because browsers slow down
// timers in hidden tabs.
export function useCountdown() {
  const [deadline, setDeadline] = useState(0)
  const [now, setNow] = useState(0)

  useEffect(() => {
    function checkClock() {
      setNow(Date.now())
    }
    const timer = setInterval(checkClock, 250)
    // Also check at once when the user comes back to this tab.
    document.addEventListener('visibilitychange', checkClock)
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', checkClock)
    }
  }, [])

  // Only the time left comes from the server, so a wrong clock on this device
  // does not matter. At least 1 second, so that asking the server again at
  // zero can never become a fast loop.
  function startCountdown(seconds) {
    setDeadline(Date.now() + Math.max(1, seconds) * 1000)
    setNow(Date.now())
  }

  const secondsLeft = Math.max(0, Math.ceil((deadline - now) / 1000))
  return { secondsLeft, startCountdown }
}
