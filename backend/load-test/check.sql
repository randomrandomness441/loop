-- Every rule must have 0 violations. "confirmed" holds each booking that a user was told about.
SELECT 'confirmed booking is not in the database' AS rule, count(*) AS violations
FROM confirmed c LEFT JOIN slots s ON s.id = c.slot_id AND s.user_id = c.user_id AND s.status = 'BOOKED'
WHERE s.id IS NULL
UNION ALL
SELECT 'slot confirmed to more than one user', count(*)
FROM (SELECT slot_id FROM confirmed GROUP BY slot_id HAVING count(DISTINCT user_id) > 1) AS twice
UNION ALL
SELECT 'booked in the database but never confirmed', count(*)
FROM slots s WHERE s.status = 'BOOKED' AND NOT EXISTS
    (SELECT 1 FROM confirmed c WHERE c.slot_id = s.id AND c.user_id = s.user_id)
UNION ALL
SELECT 'user with overlapping bookings', count(*)
FROM slots a JOIN slots b ON a.user_id = b.user_id AND a.id < b.id
    AND a.starts_at < b.ends_at AND b.starts_at < a.ends_at
WHERE a.status = 'BOOKED' AND b.status = 'BOOKED'
UNION ALL
SELECT 'user with more than one active slot', count(*)
FROM (SELECT user_id FROM slots WHERE status IN ('HELD', 'PAYING') GROUP BY user_id HAVING count(*) > 1) AS twice
UNION ALL
SELECT 'user, deadline or payment does not fit the status', count(*)
FROM slots WHERE (user_id IS NULL) <> (status = 'AVAILABLE')
    OR (hold_expires_at IS NULL) <> (status IN ('AVAILABLE', 'BOOKED'))
    OR (payment_status IS NOT DISTINCT FROM 'PAID') <> (status = 'BOOKED');
