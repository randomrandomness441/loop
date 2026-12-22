-- Lets a GiST index compare a plain bigint with "=", which the exclusion constraint on slots needs.
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE users (
    id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text NOT NULL
);

CREATE TABLE clinics (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name      text NOT NULL,
    address   text NOT NULL,
    country   text NOT NULL,
    time_zone text NOT NULL
);

CREATE TABLE doctors (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name      text NOT NULL,
    specialty text NOT NULL
);

CREATE TABLE slots (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    clinic_id       bigint NOT NULL REFERENCES clinics,
    doctor_id       bigint NOT NULL REFERENCES doctors,
    starts_at       timestamptz NOT NULL,
    ends_at         timestamptz NOT NULL,
    status          text NOT NULL,
    user_id         bigint REFERENCES users,
    hold_expires_at timestamptz, -- deadline of the hold, then of the payment window
    payment_status  text,

    -- One slot per clinic, and per doctor, at a time.
    CONSTRAINT slots_clinic_id_starts_at_key UNIQUE (clinic_id, starts_at),
    CONSTRAINT slots_doctor_id_starts_at_key UNIQUE (doctor_id, starts_at),

    CONSTRAINT slots_last_30_minutes CHECK (ends_at = starts_at + interval '30 minutes'),

    -- No two rows may have the same user AND overlapping times.
    -- The range includes its start but not its end, so 10:00-10:30 and 10:30-11:00 do not overlap.
    -- Free slots have a null user_id, which never equals anything, so they are ignored.
    CONSTRAINT slots_no_overlap_per_user
        EXCLUDE USING gist (user_id WITH =, tstzrange(starts_at, ends_at) WITH &&),

    -- A CHECK also passes when its result is NULL, and "payment_status = 'PAID'" is NULL for a null payment_status.
    -- IS NULL, IS NOT NULL and IS NOT DISTINCT FROM are always true or false, so a null cannot slip through.
    CONSTRAINT slots_columns_agree CHECK (
        (status = 'AVAILABLE' AND user_id IS NULL AND hold_expires_at IS NULL AND payment_status IS NULL)
        OR (status = 'HELD' AND user_id IS NOT NULL AND hold_expires_at IS NOT NULL AND payment_status IS NULL)
        OR (status = 'PAYING' AND user_id IS NOT NULL AND hold_expires_at IS NOT NULL
            AND (payment_status IS NULL OR payment_status = 'FAILED'))
        OR (status = 'BOOKED' AND user_id IS NOT NULL AND hold_expires_at IS NULL
            AND payment_status IS NOT DISTINCT FROM 'PAID')
    )
);

-- A user holds or pays for at most one slot at a time, but can have many booked ones.
CREATE UNIQUE INDEX slots_one_active_per_user ON slots (user_id) WHERE status IN ('HELD', 'PAYING');
