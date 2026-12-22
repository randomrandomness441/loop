// Shown when the time for a slot runs out and nothing is still being decided.
export function expiredMessage(slot) {
  if (slot.status === 'PAYING') {
    return 'Your payment time is up. You have not been charged. Please pick a slot again.'
  }
  return 'Your hold expired. You have not been charged. Please pick a slot again.'
}
