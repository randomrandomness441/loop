# Problem
Patients in any country want to book a 30-minute slot with a doctor at a clinic. Popular doctors attract many users at the same moment, so several people may try to take the same slot. A slot must never be booked twice, and nobody should pay for a slot they do not get.

# Users and roles
- Patient: the only role. Browses clinics, holds a slot, pays, gets a booking.
- There is no login. The user picks who they are from a few seeded users, and the UI sends that id in the `X-User-Id` header. This is not secure and is for the demo only.

# Features (in build order)
Each slice is built DB -> API -> UI, stopping for review after each layer.

1. **Browse**: pick a user, pick a clinic, see the clinic page with its upcoming slots. Each slot shows its doctor, time and status.
2. **Hold a slot**: click a free slot, then click Hold. The slot is held for 8 minutes and the payment screen opens with a countdown and a Pay now button.
3. **Pay and book**: clicking Pay now starts a 3-minute payment window with mock "Payment succeeds" and "Payment fails" buttons. Success shows "Slot booked". After a failure the user sees "Payment failed. You can try again." and can retry until the 3 minutes end. Retries never add time.

One slot is for one patient. Clicking a slot only highlights it in the browser; the hold starts when the user clicks Hold.

## When time runs out
- A clearly visible timer box counts down the time left, first for the hold and then for the payment window. It does not block the page.
- If the user leaves the payment screen during a hold, the timer box stays visible on every page (clinic list, any clinic), with a button to continue. At zero it disappears and the same message is shown on the page they are on.
- The browser's own countdown triggers the redirect. It does not wait for the cleanup job or any server answer. At the same moment it sends the release request, then loads the slots. If the release request fails, nothing is shown: the cleanup job frees the row.
- Browsers slow down timers in hidden tabs, so the deadline is also checked the moment the user returns to the tab.
- Hold reaches zero: the user is sent to the clinic page automatically with "Your hold expired. You have not been charged. Please pick a slot again." The slots are reloaded.
- Payment window reaches zero with no request running: same redirect, with "Your payment time is up. You have not been charged. Please pick a slot again."
- Payment window reaches zero while a request is running: no redirect. Show "Confirming your payment..." and wait for the answer.
- If an answer is lost (network failure), the UI asks `GET /api/slots/{id}` what happened. It never claims "not charged" while the result is unknown.
- The backend checks every deadline itself. On a 409 the UI goes to the clinic page with the server's message.
- If the same user booked the slot in another tab, the timer box goes away and no expiry message is shown.
- If the user reloads the browser, they return to the start. Their slot is marked as theirs, and clicking it continues with the time that was left.

# Data model
Postgres. All ids are generated `bigint` primary keys. All columns are `NOT NULL` unless marked nullable. Times are `timestamptz`.

| Table | Columns | Constraints |
|---|---|---|
| `users` | id, name | |
| `clinics` | id, name, address, country, time_zone | time_zone is a name such as `Asia/Kolkata` |
| `doctors` | id, name, specialty | |
| `slots` | id, clinic_id, doctor_id, starts_at, ends_at, status, user_id (nullable), hold_expires_at (nullable), payment_status (nullable) | FKs to clinics, doctors and users; UNIQUE (clinic_id, starts_at); UNIQUE (doctor_id, starts_at); partial UNIQUE (user_id) where status is `HELD` or `PAYING`; exclusion constraint on user_id and the time range; CHECKs below |

- A slot always lasts 30 minutes: CHECK ends_at = starts_at + 30 minutes. It is stored because the exclusion constraint needs it.
- The exclusion constraint needs the `btree_gist` extension, which ships with Postgres.
- The booking is stored on the slot row. There is no bookings table and no history for now.
- `slots` CHECK, so that the four columns always agree:

| status | user_id | hold_expires_at | payment_status |
|---|---|---|---|
| `AVAILABLE` | null | null | null |
| `HELD` | set | set | null |
| `PAYING` | set | set (end of the payment window) | null (no answer yet) or `FAILED` |
| `BOOKED` | set | null | `PAID` |

- `hold_expires_at` is the deadline of the current state: 8 minutes after the hold, then 3 minutes after Pay now.

- Each slot has exactly one doctor, and a clinic has one slot at a given time. Doctors are mocked: slots arrive with the doctor already assigned. Partly overlapping slots (10:00 and 10:15) are the job of a separate doctor service.
- Times are stored as exact moments and shown in the clinic's time zone, with the zone labelled.
- Seed data: 3 users, 3 clinics in different countries (India, Nepal, UK), 3 doctors (one per clinic), slots for the 30 days after the database is created. Run `make reset-db` when the slots run out; this wipes all bookings.

# Rules that must always be true
- **A slot has at most one holder or booking.** One row per slot, changed by a conditional `UPDATE` that checks the current status.
- **A user can book many slots, but never two that overlap in time**, even at different clinics. 10:00-10:30 and 16:00-16:30 is fine; so is 10:00-10:30 and 10:30-11:00. Exclusion constraint on user_id and `tstzrange(starts_at, ends_at)`. It is checked when the hold is taken, so a clash is never found at payment time.
- **A user has at most one slot in `HELD` or `PAYING`.** Partial UNIQUE (user_id). Picking another slot releases a `HELD` one. While a payment is in progress, picking another slot is a 409, so money is never in flight for a released slot.
- **One doctor per slot, and one slot per clinic at a time.** `doctor_id` is NOT NULL; UNIQUE (clinic_id, starts_at); UNIQUE (doctor_id, starts_at).
- **Status, user, expiry and payment always agree.** CHECK on `slots`.
- **A hold lasts 8 minutes and a payment window 3 minutes, and nothing extends them.** So a slot is locked for at most 11 minutes. Both lengths are settings, so tests can shorten them. Deadlines are set and compared using the database clock. An expired `HELD` or `PAYING` slot is shown as `AVAILABLE` and the next hold may take it over, whether or not the row has been cleaned up.
- **Only the holder can pay, and only before the deadline.** Starting a payment and finishing it both check status, user_id and hold_expires_at in the `UPDATE`.
- **A slot that has started cannot be held.** Checked in the hold `UPDATE`. A hold taken before the start can still be paid until it expires.
- **Repeating a request does no harm.** Repeating a hold, a payment start or a successful finish returns the current slot without changing any deadline.

## Cleanup job
A Spring `@Scheduled` job runs every minute and sets every expired `HELD` or `PAYING` slot back to `AVAILABLE`, clearing its user, deadline and payment status.
- One conditional `UPDATE` that checks the status and the deadline, so it can never release a booked slot or a new hold.
- It skips rows locked by another transaction (`FOR UPDATE SKIP LOCKED`), so it cannot deadlock with holds or payments. The next run picks them up.
- It is for users who closed the tab or lost their connection. If the user is still on the page, the browser asks for the release at zero (`POST /api/slots/{id}/release`).
- Queries always check the deadline themselves, so an expired slot is shown as `AVAILABLE` and can be held before either of these has run.
- Several app servers may run the job at once: `SKIP LOCKED` gives them different rows, and the status and deadline check makes a second update change nothing.

## Hold transaction
1. Lock the user's row (`SELECT ... FOR UPDATE`), so one user's requests run one at a time.
2. Lock the requested slot and any slot the user has in `HELD` or `PAYING`, in id order. The fixed order prevents deadlocks when two users swap slots.
3. If the user has a booking that overlaps the requested slot, return 409.
4. If the user already has this slot in `HELD` or `PAYING` and it has not expired, return it. If they have another slot in `PAYING` that has not expired, return 409.
5. Release the user's other `HELD` slot, or their other `PAYING` slot if it has expired.
6. Run the conditional `UPDATE`: take the slot if it has not started and is `AVAILABLE`, or `HELD` or `PAYING` with an expired deadline.
7. If no row changed, roll back everything (the user keeps their old hold) and return 409.

# Status changes
| From | To | When |
|---|---|---|
| `AVAILABLE` | `HELD` | User clicks Hold (8 minutes) |
| `HELD` | `PAYING` | Holder clicks Pay now before the hold expires (3 minutes) |
| `PAYING` | `PAYING`, payment `FAILED` | Payment fails before the deadline; the deadline does not move |
| `PAYING` | `BOOKED` | Payment succeeds before the deadline |
| `HELD` | `AVAILABLE` | The holder picks another slot |
| `HELD` or `PAYING` (expired) | `AVAILABLE` | The user's browser asks for the release at zero, or the cleanup job within about a minute |
| `HELD` or `PAYING` (expired) | `HELD` | Any user clicks Hold on it before the cleanup job reached it |

`BOOKED` is final. Everything else is a 409.

# Code structure
Controller -> service -> repository. Spring Data JPA (Hibernate) for entities and repositories; Flyway still owns the schema.

- `BookingService`: the only class that changes a slot's status. Methods `hold`, `startPayment`, `finishPayment` , `release` (one slot, asked by the browser) and `releaseExpired` (the cleanup job).
- `ClinicService`: lists clinics and their slots.
- `UserService`: mock, reads the seeded users.
- No doctor service: the doctor comes with the slot.
- Status changes use conditional `UPDATE` queries in `SlotRepository`, never load-change-save with setters. Two requests could both load a free slot and both save it.

# API
Lists take `page` (from 0) and `size` (default 20, max 100). Invalid values return 400.

| Method | Path | Success | Errors |
|---|---|---|---|
| GET | `/api/users` | 200, page of users | 400 |
| GET | `/api/clinics` | 200, page of clinics | 400 |
| GET | `/api/clinics/{id}/slots` | 200, page of upcoming slots, earliest first, with doctor, status, `mine` and the clinic's time zone | 400, 404 clinic |
| POST | `/api/slots/{id}/hold` | 200, slot | 400 user, 404 slot, 409 |
| POST | `/api/slots/{id}/payment/start` | 200, slot in `PAYING` | 400 user, 404 slot, 409 |
| POST | `/api/slots/{id}/payment/finish` | 200, slot: `BOOKED`, or still `PAYING` with payment `FAILED` | 400 user or body, 404 slot, 409 |
| POST | `/api/slots/{id}/release` | 200, slot | 400 user, 404 slot |
| GET | `/api/slots/{id}` | 200, slot | 400 user, 404 slot |

- Release frees the slot only if it is the caller's `HELD` or `PAYING` slot and its deadline has passed, checked in one conditional `UPDATE`. Otherwise nothing changes. Both cases return the current slot with 200, so repeating it is safe.
- Every slot endpoint needs `X-User-Id`. A missing or unknown user is a 400.
- The finish body is `{"success": true}` or `{"success": false}`; it stands in for the payment provider's answer.
- Every page is `{"items": [...], "page": 0, "size": 20, "hasNext": false}`.
- User: `{"id", "name"}`. Clinic: `{"id", "name", "address", "country", "timeZone"}`.
- Slot, the same shape in all slot endpoints: `{"id", "clinicId", "doctor": {"id", "name", "specialty"}, "startsAt", "endsAt", "timeZone", "status", "mine", "paymentStatus", "secondsLeft"}`. Times are UTC ISO strings. An expired hold is returned as `AVAILABLE` with `mine` false. `paymentStatus` is null unless the slot is the caller's. `secondsLeft` is null unless the slot is the caller's `HELD` or `PAYING` slot.
- Starting or finishing a payment for a slot you already booked returns it as `BOOKED`, whatever the body says.
- `secondsLeft` is calculated by the database, so a wrong clock on the user's device does not affect the countdown.
- Other users' ids are never returned; `mine` says whether the slot belongs to the caller.

409 messages:
- Slot held or booked by someone else: "This slot was just taken. Please pick another."
- User has a booking that overlaps this slot: "You already have a booking at this time: Lakeside Clinic, 23 Dec, 12:00 (Asia/Kolkata)." It names the earliest booking that overlaps, in the time zone of that clinic, because the same moment can look like a different time at the clinic the user is viewing.
- Slot has started: "This slot has already started."
- User has a payment in progress for another slot: "You have a payment in progress. Please finish it first."
- Starting a payment without an active hold: "Your hold expired. You have not been charged. Please pick a slot again."
- Finishing with success without an active payment window: "Your payment arrived too late and the slot was released. You will be refunded." (The refund is only this message.)
- Finishing with failure without an active payment window: "Your payment time is up. You have not been charged. Please pick a slot again."

The clinic page refreshes its slots every 2 seconds, so every user sees changes made by others. Clicking a selected slot again unselects it, and a selected slot that somebody else takes is no longer selected.

After a 409 the UI shows the message on the clinic page and reloads the slots.

# Test cases
"Pays" means start and then finish the payment.

Written before the code, and run against real Postgres. Concurrency tests use real parallel threads. Once a test passes, break its rule on purpose (for example, remove the status check from the `UPDATE`), confirm the test fails, then restore the code.

| # | Problem | Test | Must be true |
|---|---|---|---|
| 1 | Two users take the same slot | 20 users hold one free slot at once | One 200, nineteen 409s; the slot belongs to the winner |
| 2 | Many users race for an expired hold | 20 users hold one slot with an expired hold at once | One 200, nineteen 409s |
| 3 | Taking an active hold | User B holds a slot that A is holding | B gets 409; A's hold is unchanged |
| 4 | Taking a booked slot | User B holds a slot that A booked | B gets 409; A's booking is unchanged |
| 5 | User abandons payment | A's hold expires, then the slots are listed and B holds it | Listed as `AVAILABLE`; B gets 200 |
| 6 | Late payment, slot still free | A pays after the hold expired | 409; slot is not booked |
| 7 | Late payment, slot taken over | A's hold expires, B holds it, then A pays | A gets 409; B's hold is unchanged |
| 8 | Paying for someone else's hold | B pays for the slot A is holding | B gets 409; A's hold is unchanged |
| 9 | Paying without a hold | A pays for a free slot | 409; slot stays free |
| 10 | Double-click on payment | A sends the same successful payment twice at once | Both 200; one booking |
| 11 | Double-click on hold | A holds the same slot twice | Both 200; the expiry time does not move |
| 12 | Payment fails, then retry | A starts paying and fails, B tries to hold the slot, then A finishes with success | After the failure the slot is still A's with the same deadline; B gets 409; A's retry gives `BOOKED` |
| 13 | One user takes two slots | A holds two different slots at once | A ends up with exactly one slot; no 500 |
| 14 | User books several slots | A books 10:00-10:30, then holds and pays for 16:00-16:30 and 10:30-11:00 | All three are booked by A |
| 15 | User changes slot | A holds slot 1, then holds free slot 2 | Slot 1 is free; slot 2 is held |
| 16 | User changes to a taken slot | A holds slot 1, then tries slot 2 held by B | 409; A keeps slot 1 |
| 17 | Two users swap slots | A and B hold a slot each and try to take each other's at once, repeated 50 times | No deadlock and no 500; both keep their own slot |
| 18 | Slot in the past | A holds a slot that has started | 409; it is also not listed |
| 19 | Status and columns disagree | Insert a `BOOKED` slot without a user directly in SQL | The database rejects it |
| 20 | Time zones | List a slot at 10:00 in Nepal (UTC+5:45) | Returned as 04:15 UTC with zone `Asia/Kathmandu` |
| 21 | Failed payment, then time runs out | A's payment fails, the window expires, then B holds the slot | B gets 200 with a null payment status; A's next finish gets 409 |
| 22 | Two slots at the same time | Insert a second slot for the same clinic, or the same doctor, at the same time directly in SQL | The database rejects both |
| 23 | Overlapping bookings | A books a slot, then holds one at another clinic that partly overlaps it (15 minutes apart) | 409; the other slot stays free. Doing the same directly in SQL is rejected by the database |
| 24 | Bad input | Unknown user, clinic or slot; missing body; invalid page | 400 or 404 as in the API table, with a readable `detail` |
| 25 | Pay now just before the hold ends | A starts paying with 1 second of hold left; the old hold deadline passes; B tries to hold it; A finishes with success | B gets 409; A gets `BOOKED` |
| 26 | Repeated Pay now | A starts paying twice | Both 200; the deadline does not move |
| 27 | Payment arrives too late | A's window expires, B holds the slot, A finishes with success | A gets 409 with the refund message; B's hold is unchanged |
| 28 | Picking another slot while paying | A is paying for slot 1 and holds slot 2 | 409; slot 1 unchanged. After slot 1's window expires, holding slot 2 works |
| 29 | Finish without start | A holds a slot and sends finish without start | 409; not booked |
| 30 | Pay and take over at the same moment | At the deadline, A finishes with success while B holds, repeated 50 times | Never both; the slot matches whoever got a 200 (both can lose if B is just early and A just late); no 500 |
| 31 | Nobody comes back | A's hold expires, and A's payment window on another run; no other request is made; the cleanup job runs | The row itself is `AVAILABLE` with user, deadline and payment status empty |
| 32 | Cleanup touches only expired slots | The job runs with an active hold, an active payment window and a booking present | None of them change |
| 33 | Cleanup during holds and payments | The job runs repeatedly while users hold, swap and pay at the deadline | No deadlock, no 500, no booking lost |
| 34 | Release at zero | A's hold expires and A sends release; the same for a payment window | The row itself is `AVAILABLE` without the cleanup job |
| 35 | Release changes nothing it should not | Release on A's active hold, active payment window and booking; B releases A's expired hold; A releases after B took the slot | No row changes; 200 each time |

## Load test
Many simulated users (Gatling) browse, race for a few popular slots, abandon holds, fail, retry, pay late and double-click, with short time limits so that holds expire during the run. It uses its own database, never the sample data. During and after the run, check:
- No 5xx responses, and only the 409 messages listed above.
- Every `BOOKED` answer matches a slot booked by that user, and no slot was ever confirmed to two users.
- No user has overlapping bookings, or more than one slot in `HELD` or `PAYING`.
- After all deadlines pass, every slot that is not booked can be held again.

## UI tests
(Vitest and React Testing Library, with a fake clock and a fake API):
- When a payment fails, the user stays on the payment screen, sees the message and can retry; the countdown does not restart.
- When the countdown reaches zero, the user lands on the clinic page with the expiry message and fresh slots, without clicking anything.
- The timer box is visible on the payment screen, and on the clinic page after going back during a hold; there too, reaching zero shows the message and reloads the slots.
- When the deadline passes in a hidden tab, returning to the tab redirects immediately.
- At zero the release request is sent once, and the redirect happens even if that request hangs or fails. It is not sent while a payment request is still running.
- When a payment returns 409, the user lands on the clinic page with the message.
- A slot shows the clinic's local time wherever the user is.

# Out of scope
- Real payments and refunds
- Signup, login and security
- Cancelling or changing a booking, and booking history
- Doctor schedules (doctor service), and several doctors at one clinic at the same time
- Admin screens; creating clinics, doctors or slots in the UI
- Notifications
