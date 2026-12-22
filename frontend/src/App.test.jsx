// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import App from './App'

const HOLD_EXPIRED = 'Your hold expired. You have not been charged. Please pick a slot again.'
const PAYMENT_EXPIRED = 'Your payment time is up. You have not been charged. Please pick a slot again.'
const LIST = 'GET /api/clinics/1/slots?page=0'
const HOLD = 'POST /api/slots/7/hold'
const START = 'POST /api/slots/7/payment/start'
const FINISH = 'POST /api/slots/7/payment/finish'
const CHECK = 'GET /api/slots/7'
const RELEASE = 'POST /api/slots/7/release'

const users = [{ id: 1, name: 'Asha' }, { id: 2, name: 'Ben' }]
const clinic = { id: 1, name: 'Test Clinic', address: '1 Test Road', country: 'Nepal', timeZone: 'Asia/Kathmandu' }
const freeSlot = {
  id: 7,
  clinicId: 1,
  doctor: { id: 1, name: 'Dr Test', specialty: 'General practice' },
  startsAt: '2027-01-04T04:15:00Z',
  endsAt: '2027-01-04T04:45:00Z',
  timeZone: 'Asia/Kathmandu',
  status: 'AVAILABLE',
  mine: false,
  paymentStatus: null,
  secondsLeft: null,
}
const heldSlot = { ...freeSlot, status: 'HELD', mine: true, secondsLeft: 480 }
const payingSlot = { ...heldSlot, status: 'PAYING', secondsLeft: 180 }
const failedSlot = { ...payingSlot, paymentStatus: 'FAILED' }
const bookedSlot = { ...freeSlot, status: 'BOOKED', mine: true, paymentStatus: 'PAID' }

// The fake API: what each request gets back, and every request that was made.
let answers
let requests

function ok(body) {
  return { ok: true, status: 200, json: async () => body }
}

function conflict(detail) {
  return { ok: false, status: 409, json: async () => ({ status: 409, detail }) }
}

function pageOf(...items) {
  return ok({ items, page: 0, size: 20, hasNext: false })
}

// An answer that the test sends later, by calling send(...).
function lateAnswer() {
  let send
  const answer = new Promise((resolve) => (send = resolve))
  return { answer, send }
}

function countRequests(name) {
  return requests.filter((request) => request.name === name).length
}

// Moves the fake clock forward and lets React finish its work.
async function wait(seconds) {
  await act(() => vi.advanceTimersByTimeAsync(seconds * 1000))
}

async function click(buttonName) {
  fireEvent.click(screen.getByRole('button', { name: buttonName }))
  await wait(0)
}

async function pickUser(id) {
  fireEvent.change(screen.getByRole('combobox'), { target: { value: String(id) } })
  await wait(0)
}

async function openClinic() {
  render(<App />)
  await wait(0)
  await pickUser(1)
  await click(/Test Clinic/)
}

async function openHold() {
  await openClinic()
  await click(/10:00 - 10:30/)
  await click('Hold')
  expect(countdown()).toBe('8:00')
}

async function openPayment() {
  await openHold()
  await click('Pay now')
  expect(countdown()).toBe('3:00')
}

function countdown() {
  return screen.getByRole('timer').textContent
}

// listCount is how often the slots were loaded: 2 means once more after the first time.
function expectClinicPage(message, listCount = 2) {
  expect(screen.queryByRole('timer')).toBeNull()
  expect(screen.getByRole('heading', { name: 'Test Clinic' })).toBeTruthy()
  expect(screen.getByRole('alert').textContent).toBe(message)
  expect(countRequests(LIST)).toBe(listCount)
}

// For tests where the clinic page was open long enough to refresh the slots by itself.
function expectClinicPageAfterRelease(message) {
  expectClinicPage(message, countRequests(LIST))
  const names = requests.map((request) => request.name)
  expect(names[names.indexOf(RELEASE) + 1]).toBe(LIST)
}

function expectBooked() {
  expect(screen.getByRole('heading', { name: 'Slot booked' })).toBeTruthy()
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('scrollTo', () => {}) // jsdom cannot scroll
  requests = []
  answers = {
    'GET /api/users?size=100': pageOf(...users),
    'GET /api/clinics?page=0': pageOf(clinic),
    [LIST]: pageOf(freeSlot),
    [HOLD]: ok(heldSlot),
    [START]: ok(payingSlot),
    [RELEASE]: ok(freeSlot),
  }
  vi.stubGlobal('fetch', async (url, { method, headers }) => {
    const name = `${method} ${url}`
    requests.push({ name, userId: headers['X-User-Id'] })
    if (answers[name] === 'lost') throw new Error('network down')
    return answers[name]
  })
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

// ---- Time runs out ----

test('hold reaches zero: clinic page, message and fresh slots, without clicking', async () => {
  await openHold()
  // By the time the slots are loaded again, somebody else has booked this one.
  answers[LIST] = pageOf({ ...freeSlot, status: 'BOOKED' })
  await wait(479)
  expect(countdown()).toBe('0:01')
  expect(countRequests(LIST)).toBe(1)

  await wait(1)
  expectClinicPage(HOLD_EXPIRED)
  expect(screen.getByText('Booked')).toBeTruthy()
})

test('payment window reaches zero: clinic page, its own message and fresh slots, without clicking', async () => {
  await openPayment()
  await wait(179)
  expect(countdown()).toBe('0:01')
  await wait(1)
  expectClinicPage(PAYMENT_EXPIRED)
})

test('Pay now still running when the hold reaches zero: wait, then open the payment window', async () => {
  await openHold()
  await wait(478)
  const late = lateAnswer()
  answers[START] = late.answer
  await click('Pay now')
  await wait(5)
  expect(countdown()).toBe('0:00')
  expect(screen.queryByText(HOLD_EXPIRED)).toBeNull()

  late.send(ok(payingSlot))
  await wait(0)
  expect(countdown()).toBe('3:00')
  expect(screen.getByRole('button', { name: 'Payment succeeds' })).toBeTruthy()
})

test('payment still running at zero and then succeeds: booked, never expired', async () => {
  await openPayment()
  await wait(178)
  const late = lateAnswer()
  answers[FINISH] = late.answer
  await click('Payment succeeds')
  expect(screen.getByRole('button', { name: 'Payment succeeds' }).matches(':disabled')).toBe(true)
  await wait(5)
  expect(countdown()).toBe('0:00')
  expect(screen.getByText('Confirming your payment...')).toBeTruthy()

  late.send(ok(bookedSlot))
  await wait(0)
  expectBooked()
  await wait(60)
  expectBooked()
  expect(countRequests(RELEASE)).toBe(0)
})

test('payment still running at zero and then fails: sent back as expired', async () => {
  await openPayment()
  await wait(178)
  const late = lateAnswer()
  answers[FINISH] = late.answer
  await click('Payment fails')
  await wait(5)
  late.send(ok(failedSlot))
  await wait(0)
  expectClinicPage(PAYMENT_EXPIRED)
})

test('the deadline passes in a hidden tab: returning to the tab redirects at once', async () => {
  await openHold()
  // The clock moves on, but no timer runs, as in a tab that the browser put to sleep.
  vi.setSystemTime(Date.now() + 481 * 1000)
  expect(countdown()).toBe('8:00')

  fireEvent(document, new Event('visibilitychange'))
  await wait(0)
  expectClinicPage(HOLD_EXPIRED)
})

// ---- Release request at zero ----

test('payment screen at zero: release is sent once, as this user, before the slots are loaded', async () => {
  await openHold()
  await wait(479)
  expect(countRequests(RELEASE)).toBe(0)
  await wait(1)
  await wait(10)
  expectClinicPageAfterRelease(HOLD_EXPIRED)
  expect(countRequests(RELEASE)).toBe(1)
  const release = requests.findIndex((request) => request.name === RELEASE)
  expect(requests.slice(release, release + 2)).toEqual([
    { name: RELEASE, userId: '1' },
    { name: LIST, userId: '1' },
  ])
})

test('clinic page at zero: release is sent once, before the slots are loaded', async () => {
  answers[LIST] = pageOf({ ...payingSlot, secondsLeft: 100 })
  await openClinic()
  answers[LIST] = pageOf(freeSlot)
  await wait(100)
  await wait(10)
  expectClinicPageAfterRelease(PAYMENT_EXPIRED)
  expect(countRequests(RELEASE)).toBe(1)
})

test('a release that hangs does not hold up the redirect, and the slots load after 2 seconds', async () => {
  await openHold()
  answers[RELEASE] = lateAnswer().answer
  await wait(480)
  expectClinicPage(HOLD_EXPIRED, 1) // redirected, but the slots are not loaded again yet
  expect(screen.getByText('Loading...')).toBeTruthy()

  await wait(2)
  expectClinicPage(HOLD_EXPIRED, 2)
  expect(screen.getByText('Available')).toBeTruthy()
  expect(countRequests(RELEASE)).toBe(1)
})

test('a release that fails shows no error, only the expiry message and the slots', async () => {
  await openHold()
  answers[RELEASE] = 'lost'
  await wait(480)
  await wait(0)
  expectClinicPage(HOLD_EXPIRED)
  expect(screen.getByText('Available')).toBeTruthy()
})

test('release is not sent while a payment is running, only once it is known to have failed', async () => {
  await openPayment()
  await wait(178)
  const late = lateAnswer()
  answers[FINISH] = late.answer
  await click('Payment fails')
  await wait(5)
  expect(countRequests(RELEASE)).toBe(0)
  late.send(ok(failedSlot))
  await wait(0)
  expect(countRequests(RELEASE)).toBe(1)
})

// ---- Timer box on the clinic page ----

test('going back during a hold keeps the timer box, and zero shows the message and loads the slots', async () => {
  await openHold()
  expect(screen.getByText('Slot held for you')).toBeTruthy()
  await wait(60)
  answers[LIST] = pageOf({ ...heldSlot, secondsLeft: 420 })
  await click(/Back to slots/)
  expect(screen.getByRole('heading', { name: 'Test Clinic' })).toBeTruthy()
  expect(screen.getByText('Slot held for you')).toBeTruthy()
  expect(countdown()).toBe('7:00')

  await wait(419)
  expect(countdown()).toBe('0:01')
  answers[LIST] = pageOf(freeSlot)
  await wait(1)
  expectClinicPageAfterRelease(HOLD_EXPIRED)
})

test('going back while paying keeps the timer box, with the payment message at zero', async () => {
  await openPayment()
  answers[LIST] = pageOf(payingSlot)
  await click(/Back to slots/)
  expect(countdown()).toBe('3:00')
  answers[LIST] = pageOf(freeSlot)
  await wait(180)
  expectClinicPageAfterRelease(PAYMENT_EXPIRED)
})

test('after a browser reload the timer box comes back from the slot list, and Continue opens the payment', async () => {
  answers[LIST] = pageOf({ ...failedSlot, secondsLeft: 100 })
  await openClinic()
  expect(countdown()).toBe('1:40')
  await wait(1)
  await click('Continue')
  expect(countdown()).toBe('1:39')
  expect(screen.getByRole('button', { name: 'Payment succeeds' })).toBeTruthy()
  expect(countRequests(HOLD)).toBe(0) // continuing never takes a new hold
})

test('going back after a lost payment answer: at zero the server is asked before anything is claimed', async () => {
  await openPayment()
  answers[FINISH] = 'lost'
  answers[CHECK] = ok(payingSlot)
  answers[LIST] = pageOf(payingSlot)
  await click('Payment succeeds')
  await click(/Back to slots/)
  answers[CHECK] = ok(bookedSlot)
  await wait(180)
  expect(screen.queryByText(/not been charged/)).toBeNull()
  expectBooked()
})

test('a refused hold keeps the timer box of the slot the user already has', async () => {
  const otherSlot = { ...freeSlot, id: 8, startsAt: '2027-01-04T05:15:00Z', endsAt: '2027-01-04T05:45:00Z' }
  answers[LIST] = pageOf(payingSlot, otherSlot)
  answers['POST /api/slots/8/hold'] = conflict('Message from the server.')
  await openClinic()
  await click(/11:00 - 11:30/)
  await click('Hold')
  expect(screen.getByRole('alert').textContent).toBe('Message from the server.')
  expect(countdown()).toBe('3:00')
})

test('a slot list that arrives late cannot undo a payment that has started since', async () => {
  await openHold()
  const late = lateAnswer()
  answers[LIST] = late.answer
  await click(/Back to slots/)
  await click('Continue')
  await click('Pay now')
  late.send(pageOf(heldSlot))
  await wait(0)
  expect(countdown()).toBe('3:00')
  expect(screen.getByRole('button', { name: 'Payment succeeds' })).toBeTruthy()
})

// ---- Paying ----

test('the payment buttons appear only after Pay now', async () => {
  await openHold()
  expect(screen.queryByRole('button', { name: 'Payment succeeds' })).toBeNull()
  await wait(60)
  expect(countdown()).toBe('7:00')
  await click('Pay now')
  expect(countdown()).toBe('3:00')
  expect(screen.queryByRole('button', { name: 'Pay now' })).toBeNull()
  expect(screen.getByRole('button', { name: 'Payment succeeds' })).toBeTruthy()
})

test('a failed payment stays on the screen, keeps the countdown running, and can be retried', async () => {
  await openPayment()
  await wait(60)
  // secondsLeft is 180 in this answer on purpose: the screen must not restart from it.
  answers[FINISH] = ok(failedSlot)
  await click('Payment fails')
  expect(screen.getByRole('alert').textContent).toBe('Payment failed. You can try again.')
  expect(countdown()).toBe('2:00')

  await wait(30)
  expect(countdown()).toBe('1:30')
  answers[FINISH] = ok(bookedSlot)
  await click('Payment succeeds')
  expectBooked()
})

// ---- 409 answers ----

test('409 from hold: message from the server and fresh slots', async () => {
  await openClinic()
  await click(/10:00 - 10:30/)
  answers[HOLD] = conflict('Message from the server.')
  await click('Hold')
  expectClinicPage('Message from the server.')
})

test('409 from Pay now: clinic page with the message from the server', async () => {
  await openHold()
  answers[START] = conflict('Message from the server.')
  await click('Pay now')
  expectClinicPage('Message from the server.')
})

test('409 from payment: clinic page with the message from the server', async () => {
  await openPayment()
  answers[FINISH] = conflict('Message from the server.')
  await click('Payment succeeds')
  expectClinicPage('Message from the server.')
})

// ---- Lost answers ----

test('lost payment answer: the server is asked, and says it is booked', async () => {
  await openPayment()
  answers[FINISH] = 'lost'
  answers[CHECK] = ok(bookedSlot)
  await click('Payment succeeds')
  expect(countRequests(CHECK)).toBe(1)
  expect(countRequests(FINISH)).toBe(1)
  expectBooked()
})

test('lost payment answer and no connection: nothing is claimed at zero, and Check again finds the booking', async () => {
  await openPayment()
  answers[FINISH] = 'lost'
  answers[CHECK] = 'lost'
  await click('Payment succeeds')
  await wait(200)
  expect(screen.queryByText(/not been charged/)).toBeNull()
  expect(countRequests(RELEASE)).toBe(0)

  answers[CHECK] = ok(bookedSlot)
  await click('Check again')
  expectBooked()
})

test('lost payment answer, not booked yet: can retry, and the server is asked again at zero', async () => {
  await openPayment()
  answers[FINISH] = 'lost'
  answers[CHECK] = ok(payingSlot)
  await click('Payment succeeds')
  expect(screen.getByRole('alert').textContent).toContain('Cannot reach the server')
  expect(screen.getByRole('button', { name: 'Payment succeeds' }).matches(':disabled')).toBe(false)

  answers[CHECK] = ok(freeSlot)
  await wait(180)
  expect(countRequests(CHECK)).toBe(2)
  // The lost payment may have arrived too late, so "not charged" would be a guess.
  expectClinicPage('Your payment time is up and the slot was not booked. If you were charged, you will be refunded.')
})

test('lost Pay now answer: the server is asked, and the payment window opens with the time left', async () => {
  await openHold()
  answers[START] = 'lost'
  answers[CHECK] = ok({ ...payingSlot, secondsLeft: 170 })
  await click('Pay now')
  expect(countdown()).toBe('2:50')
  expect(screen.queryByRole('alert')).toBeNull()
  expect(screen.getByRole('button', { name: 'Payment succeeds' })).toBeTruthy()
})

// ---- Clinic page ----

test('clicking the slot of a running payment opens it with the time that was left', async () => {
  answers[LIST] = pageOf({ ...payingSlot, secondsLeft: 100 })
  await openClinic()
  await click(/Payment in progress/)
  expect(countdown()).toBe('1:40')
  expect(screen.getByRole('button', { name: 'Payment succeeds' })).toBeTruthy()
})

test('times are in the time zone of the clinic, not of the browser', async () => {
  vi.stubEnv('TZ', 'America/New_York')
  expect(new Date(freeSlot.startsAt).getHours()).toBe(23) // this "browser" really is in New York
  // 18:30 UTC on 4 January is already 5 January in Nepal.
  const lateSlot = { ...freeSlot, id: 8, startsAt: '2027-01-04T18:30:00Z', endsAt: '2027-01-04T19:00:00Z' }
  answers[LIST] = pageOf(freeSlot, lateSlot)
  await openClinic()
  expect(screen.getByText('Asia/Kathmandu')).toBeTruthy()
  expect(screen.getByText('10:00 - 10:30')).toBeTruthy()
  expect(screen.getByText('00:15 - 00:45')).toBeTruthy()
  const days = screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent)
  expect(days).toEqual([expect.stringContaining('4 January'), expect.stringContaining('5 January')])
  vi.unstubAllEnvs()
})

test('every booking of the user is marked, and another free slot can still be picked', async () => {
  const slotAt = (id, hour, changes) => ({
    ...freeSlot,
    id,
    startsAt: `2027-01-04T${hour}:15:00Z`,
    endsAt: `2027-01-04T${hour}:45:00Z`,
    ...changes,
  })
  answers[LIST] = pageOf(
    slotAt(1, '05', { status: 'BOOKED', mine: true }),
    slotAt(2, '06', { status: 'BOOKED', mine: true }),
    slotAt(3, '07', { status: 'BOOKED' }),
    slotAt(4, '08', { status: 'HELD' }),
    slotAt(5, '09', { status: 'PAYING' }),
    freeSlot,
  )
  await openClinic()
  const booked = screen.getAllByRole('button', { name: /Booked/ })
  expect(booked).toHaveLength(3) // same text for everyone; the user's own two are highlighted
  expect(booked.filter((button) => button.classList.contains('mine'))).toHaveLength(2)
  const onHold = screen.getAllByRole('button', { name: /On hold/ })
  expect(onHold.map((button) => button.disabled)).toEqual([true, true])
  expect(booked.every((button) => button.disabled)).toBe(true)

  await click(/10:00 - 10:30/)
  expect(countRequests(HOLD)).toBe(0) // clicking a slot only highlights it
  await click('Hold')
  expect(countRequests(HOLD)).toBe(1)
})

test('switching user closes the payment screen and loads the slots as the new user', async () => {
  await openPayment()
  await pickUser(2)
  expect(screen.queryByRole('timer')).toBeNull()
  expect(requests.at(-1)).toEqual({ name: LIST, userId: '2' })
})

// ---- Selecting, and changes made by other users ----

test('clicking the selected slot again unselects it', async () => {
  await openClinic()
  await click(/10:00 - 10:30/)
  expect(screen.getByText('Selected')).toBeTruthy()
  await click(/10:00 - 10:30/)
  expect(screen.getByText('Available')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Hold' })).toBeNull()
})

test('changes made by another user appear without a page refresh', async () => {
  await openClinic()
  const other = { ...freeSlot, mine: false }
  for (const [status, text] of [['HELD', 'On hold'], ['PAYING', 'On hold'], ['BOOKED', 'Booked'], ['AVAILABLE', 'Available']]) {
    answers[LIST] = pageOf({ ...other, status })
    await wait(2)
    expect(screen.getByText(text)).toBeTruthy()
  }
})

test('a selected slot that another user takes is no longer selected', async () => {
  await openClinic()
  await click(/10:00 - 10:30/)
  answers[LIST] = pageOf({ ...freeSlot, status: 'HELD' })
  await wait(2)
  expect(screen.getByText('On hold')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Hold' })).toBeNull()
})

test('a slot held by the same user in another tab can be continued here', async () => {
  await openClinic()
  answers[LIST] = pageOf({ ...heldSlot, secondsLeft: 300 })
  await wait(2)
  await click(/Held for you/)
  expect(screen.getByRole('heading', { name: 'Confirm your slot' })).toBeTruthy()
  expect(countdown()).toBe('5:00')
})

// ---- The same user in two tabs ----

test('slot booked in another tab: the timer box goes away, and nobody claims it expired', async () => {
  answers[LIST] = pageOf(heldSlot)
  await openClinic()
  expect(screen.getByRole('timer')).toBeTruthy()
  answers[LIST] = pageOf(bookedSlot)
  await wait(2)
  expect(screen.queryByRole('timer')).toBeNull()
  await wait(500)
  expect(screen.queryByRole('alert')).toBeNull()
  expect(screen.getByText('Booked')).toBeTruthy()
})

test('slot booked in another tab while the payment screen is open: at zero it does not say "not charged"', async () => {
  await openHold()
  answers[RELEASE] = ok(bookedSlot)
  answers[LIST] = pageOf(bookedSlot)
  await wait(480)
  await wait(0)
  expect(screen.queryByRole('alert')).toBeNull()
  expect(screen.getByText('Booked')).toBeTruthy()
})

// ---- The timer box on every page ----

const otherClinic = { ...clinic, id: 2, name: 'Other Clinic' }
const OTHER_LIST = 'GET /api/clinics/2/slots?page=0'

async function holdThenOpenClinicList() {
  answers['GET /api/clinics?page=0'] = pageOf(clinic, otherClinic)
  answers[OTHER_LIST] = pageOf({ ...freeSlot, id: 8, clinicId: 2 })
  await openHold()
  answers[LIST] = pageOf(heldSlot)
  await click(/Back to slots/)
  await click('Back to clinics')
  expect(screen.getByRole('heading', { name: 'Choose a clinic' })).toBeTruthy()
}

test('the timer box stays on the clinic list and on another clinic, and Continue opens the right slot', async () => {
  await holdThenOpenClinicList()
  await wait(60)
  expect(countdown()).toBe('7:00')
  await click(/Other Clinic/)
  await wait(60)
  expect(screen.getByRole('heading', { name: 'Other Clinic' })).toBeTruthy()
  expect(countdown()).toBe('6:00')

  await click('Continue')
  expect(screen.getByText('Test Clinic, 1 Test Road')).toBeTruthy()
  await click(/Back to slots/)
  expect(screen.getByRole('heading', { name: 'Test Clinic' })).toBeTruthy()
})

test('time runs out on the clinic list: message there, and the slot is released once', async () => {
  await holdThenOpenClinicList()
  await wait(480)
  expect(screen.getByRole('alert').textContent).toBe(HOLD_EXPIRED)
  expect(screen.queryByRole('timer')).toBeNull()
  expect(screen.getByRole('heading', { name: 'Choose a clinic' })).toBeTruthy()
  expect(countRequests(RELEASE)).toBe(1)
})

test('a slot held by the same user in another tab shows the timer box here too', async () => {
  await openClinic()
  expect(screen.queryByRole('timer')).toBeNull()
  answers[LIST] = pageOf({ ...heldSlot, secondsLeft: 300 })
  await wait(2)
  expect(countdown()).toBe('5:00')
  await wait(100)
  expect(countdown()).toBe('3:20') // the refresh does not restart it
})
