# Commands
- Start database: `make db` (Postgres 17 in Docker; `make reset-db` wipes it)
- Run app: `make backend` and `make frontend` in two terminals, then open http://localhost:5173
- Run tests: `make test` (needs the database running)

# Stack
- Backend: Java 21, Spring Boot 4.2, Spring Data JPA (Hibernate), in `backend/`. Slot status changes use conditional `UPDATE` queries, not setters
- Schema: Flyway files in `backend/src/main/resources/db/migration/`, named `V1__name.sql`
- Frontend: React with plain JavaScript (no TypeScript), Vite, in `frontend/`
- API errors are `ProblemDetail` JSON; show `detail` to the user (`frontend/src/api.js`)
- I know Java best. Keep the code simple enough that I can explain every line

# Before coding
- Read SPEC.md first. It says what to build and what must be true
- If a rule is missing or unclear, ask me. Don't guess
- For design choices, give 2 options with trade-offs. I decide
- Tell me if you think my design is wrong, and why

# While coding
- Build one slice at a time: DB -> API -> UI. Stop after each slice
- Write failing tests from SPEC.md first. Never edit a test to make it pass
- Write the simplest code that meets the spec. No extra features
- Change only the files this slice needs
- If the same fix fails twice, stop and explain the cause

# Data
- Validate in the backend, not only in the UI
- Put rules in the database where possible (UNIQUE, CHECK, foreign keys)
- Status changes check the current status in the same UPDATE
- Changes that belong together go in one transaction
- Lists are paginated
- Ask before changing the schema or adding a library

# API and UI
- Use clear status codes: 400/422 bad input, 403 not allowed, 404 not found, 409 conflict
- Show the user a readable message for every error
- Never put secrets in code

# Done means
- All tests pass, and you show me the output
- You list the files changed and why
- You tell me what you did NOT handle
