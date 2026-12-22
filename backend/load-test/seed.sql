-- Replaces the sample data in the load test database. The ids start at 1 again: BookingSimulation uses them.
TRUNCATE users, clinics, doctors, slots RESTART IDENTITY;

INSERT INTO users (name) SELECT 'Load user ' || n FROM generate_series(1, 1001) AS n;

-- 1 is the popular clinic, 2 to 6 are the others, 7 is the quiet one
INSERT INTO clinics (name, address, country, time_zone)
SELECT 'Load clinic ' || n, 'Load street', 'Nowhere', 'UTC' FROM generate_series(1, 7) AS n;
INSERT INTO doctors (name, specialty) SELECT 'Load doctor ' || n, 'Load' FROM generate_series(1, 7) AS n;

-- 30 popular slots, 400 at each other clinic and 1 at the quiet clinic.
-- Clinics with an even id start 15 minutes later, so slots at different clinics partly overlap.
INSERT INTO slots (clinic_id, doctor_id, starts_at, ends_at, status)
SELECT clinic, clinic, starts_at, starts_at + interval '30 minutes', 'AVAILABLE'
FROM (SELECT clinic, date_trunc('hour', now()) + interval '1 day'
                     + (clinic % 2 = 0)::int * interval '15 minutes' + n * interval '30 minutes' AS starts_at
      FROM generate_series(1, 7) AS clinic, generate_series(1, 400) AS n
      WHERE n <= CASE clinic WHEN 1 THEN 30 WHEN 7 THEN 1 ELSE 400 END) AS new_slots;

-- The first popular slots start during the run, so that some holds find a slot that has just started
UPDATE slots SET starts_at = now() + id * interval '20 seconds',
                 ends_at = now() + id * interval '20 seconds' + interval '30 minutes'
WHERE clinic_id = 1 AND id <= 3;

CREATE TABLE confirmed (user_id bigint NOT NULL, slot_id bigint NOT NULL);
