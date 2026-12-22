# Clinic slot booking

Pick a clinic, hold a 30-minute slot, pay, and get the booking. Many users can try to take the same slot at the same moment, and exactly one of them gets it.

Payment and login are mocks: you choose a user from a list, and two buttons stand in for the payment provider.

**Stack:** Java 21, Spring Boot, Spring Data JPA, Postgres 17, Flyway, React, Vite.

## Run it

You need Java 21, Node.js, Docker and `make`.

```
make setup      # first time only: creates .env and installs the frontend packages
make db         # starts Postgres
make backend    # in one terminal
make frontend   # in another terminal
```

Open http://localhost:5173.

To see two users compete, open it in two tabs, choose a different user in each, and hold the same slot.

## How a slot changes

```
AVAILABLE -> HELD (8 minutes) -> PAYING (3 minutes) -> BOOKED
```

- A failed payment can be retried until the 3 minutes end. Retries never add time.
- If the time runs out in `HELD` or `PAYING`, the slot becomes `AVAILABLE` again.

## How double booking is prevented

Each slot is one row, and every status change is one `UPDATE` that also checks the current status:

```sql
UPDATE slots SET status = 'HELD', user_id = :userId, ...
WHERE id = :slotId
  AND (status = 'AVAILABLE' OR (status IN ('HELD', 'PAYING') AND hold_expires_at <= now()))
```

If two users send this together, Postgres makes the second one wait and then checks the condition again. It no longer matches, so 0 rows change and that user gets a 409.

The database also enforces what must never happen: one user with two overlapping slots, two slots at one clinic at the same time, or a booked slot without a user.

## How expired holds are freed

1. **Every query checks the deadline**, so an expired slot can be taken immediately. Correctness depends only on this.
2. **The browser** asks the server to free the slot when its countdown reaches zero.
3. **A job runs every minute** for users who closed the tab.

## Tests

```
make test        # backend tests against real Postgres, then frontend lint, tests and build
make load-test   # 600 simulated users (Gatling), then checks the rules in the database; about 4 minutes
```

Both need `make db` first.

## Known limits

- No real login: the server trusts the `X-User-Id` header.
- No real payment: the browser reports whether the payment succeeded. With a real provider, the server must get this from the provider.
- A held slot cannot be cancelled by hand. It is freed when the user holds another slot or the time runs out.
- No booking history, cancellations or refunds.
- Open pages ask for the slots every 2 seconds. With very many users, pushing changes from the server would be cheaper.

`SPEC.md` has the full rules, API and test cases.
