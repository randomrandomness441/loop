// Every time is formatted in the clinic's time zone, never the browser's.
export function formatDay(isoTime, timeZone) {
  return new Date(isoTime).toLocaleDateString('en-GB', {
    timeZone,
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    year: 'numeric',
  })
}

export function formatTime(isoTime, timeZone) {
  return new Date(isoTime).toLocaleTimeString('en-GB', {
    timeZone,
    hour: '2-digit',
    minute: '2-digit',
  })
}
